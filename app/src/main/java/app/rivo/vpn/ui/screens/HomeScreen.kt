package app.rivo.vpn.ui.screens

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.R
import app.rivo.vpn.core.model.ConnectionStatus
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.HistoryResult
import app.rivo.vpn.core.model.MessagePreset
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.service.RivoVpnService
import app.rivo.vpn.ui.components.DetailRow
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.ProtocolBadge
import app.rivo.vpn.ui.components.RivoSectionLabel
import app.rivo.vpn.ui.components.SenderMessageCard
import app.rivo.vpn.ui.components.StatusDot
import app.rivo.vpn.ui.components.rememberSayer
import app.rivo.vpn.ui.theme.RivoColors
import app.rivo.vpn.ui.theme.RivoEasing
import app.rivo.vpn.ui.theme.motion
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    graph: AppGraph,
    onOpenLogs: () -> Unit,
    onOpenSettingsTab: () -> Unit,
    onOpenConfigsTab: () -> Unit,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    // Confirmations go through the shell's snackbar, not a system Toast.
    // rememberSayer() keeps that surface when one exists and only falls back
    // to a Toast when this screen is composed outside the app shell.
    val say = rememberSayer()

    val connState by graph.connectionStateHolder.state.collectAsStateWithLifecycle()
    val throughputSamples by graph.connectionStateHolder.throughputSamples.collectAsStateWithLifecycle()
    val settings by graph.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(
        initialValue = app.rivo.vpn.core.model.AppSettings()
    )
    val configs by graph.configRepository.configsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val history by graph.historyRepository.historyFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    val selectedConfig = remember(configs, settings.activeConfigId) {
        if (!settings.activeConfigId.isNullOrBlank()) {
            configs.firstOrNull { it.id == settings.activeConfigId }
        } else {
            null
        } ?: configs.maxByOrNull { it.updatedAt }
    }
    val connectedOrSelected = remember(configs, connState.activeConfigId, selectedConfig) {
        val byActive = connState.activeConfigId?.let { id -> configs.firstOrNull { it.id == id } }
        byActive ?: selectedConfig
    }

    // A locked file must never leak its protocol or address — not in a log, not
    // in a stage string. Arm the redactor as soon as one is selected, so Logs is
    // already scrubbed before the user connects (previously it was only armed
    // while an engine was running).
    LaunchedEffect(connectedOrSelected?.id, connectedOrSelected?.locked) {
        val cfg = connectedOrSelected
        if (cfg != null && cfg.locked) {
            Redactor.setActiveLockedConfig(cfg)
        } else {
            Redactor.clearActiveLockedSecrets()
        }
    }

    var nowSeconds by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    LaunchedEffect(connState.status, connState.sessionStartedAt) {
        if (connState.status == ConnectionStatus.CONNECTED && connState.sessionStartedAt != null) {
            while (true) {
                nowSeconds = System.currentTimeMillis() / 1000L
                delay(1000L)
            }
        }
    }

    var pendingConnectConfigId by remember { mutableStateOf<String?>(null) }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val cfgId = pendingConnectConfigId
            pendingConnectConfigId = null
            RivoVpnService.startConnect(context, cfgId)
        } else {
            pendingConnectConfigId = null
            graph.connectionStateHolder.setFailed("VPN permission was denied")
        }
    }

    fun launchVpnPermissionOrConnect(configId: String) {
        val prepareIntent = VpnService.prepare(context)
        if (prepareIntent != null) {
            pendingConnectConfigId = configId
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            RivoVpnService.startConnect(context, configId)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        val cfgId = pendingConnectConfigId
        if (cfgId != null) {
            launchVpnPermissionOrConnect(cfgId)
        }
    }

    fun handleRingTap() {
        if (settings.hapticFeedback) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        when (connState.status) {
            ConnectionStatus.CONNECTED,
            ConnectionStatus.CONNECTING,
            ConnectionStatus.RECONNECTING -> {
                RivoVpnService.startDisconnect(context)
            }
            else -> {
                val target = selectedConfig
                if (target == null) {
                    graph.connectionStateHolder.setFailed(
                        "No configuration selected. Import a .rivo file or create one in Configs."
                    )
                    return
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    pendingConnectConfigId = target.id
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    launchVpnPermissionOrConnect(target.id)
                }
            }
        }
    }

    val isConnected = connState.status == ConnectionStatus.CONNECTED
    val durationText = if (isConnected && connState.sessionStartedAt != null) {
        val elapsedSec = (nowSeconds - (connState.sessionStartedAt!! / 1000L)).coerceAtLeast(0L)
        Formatters.formatDuration(elapsedSec)
    } else {
        "--:--"
    }

    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
        Spacer(modifier = Modifier.height(12.dp))

        // 5.1 Top bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The app mark rather than a letter in a rounded box: the same
            // geometry as the launcher icon and the splash screen, so the header
            // cannot drift from the icon the user tapped.
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(RivoColors.SoftPurple),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_splash_logo),
                    contentDescription = null,
                    modifier = Modifier.size(38.dp),
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Rivo VPN",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 2.sp,
                    color = RivoColors.PrimaryText,
                )
                Text(
                    text = "Private · Encrypted · Fast",
                    style = MaterialTheme.typography.bodySmall,
                    color = RivoColors.SecondaryText,
                )
            }
            Box {
                IconButton(
                    onClick = onOpenLogs,
                    modifier = Modifier.testTag("home_logs_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Notifications,
                        contentDescription = "Logs",
                        tint = RivoColors.PrimaryText,
                    )
                }
                if (connState.status == ConnectionStatus.FAILED) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 10.dp, end = 10.dp)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(RivoColors.Error),
                    )
                }
            }
            IconButton(
                onClick = onOpenSettingsTab,
                modifier = Modifier.testTag("home_settings_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Person,
                    contentDescription = "Settings",
                    tint = RivoColors.PrimaryText,
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 5.2 No error banner.
        //
        // There used to be one here, and it printed connState.errorMessage — the
        // same string the status card below prints for the same state. A failed
        // connection therefore showed the identical sentence twice, one above the
        // other, with only the first one dismissable. The card is the better of
        // the two: it carries the state name, the colour of the state dot, and a
        // locked file's scrubbed wording. So the banner is gone rather than
        // duplicated, and FAILED is handled in exactly one place below.

        // 5.3 Status glass card
        // Never print the protocol for a locked configuration (see below); the
        // flag is read here because the subtitle text needs it.
        val lockedActive = connState.activeLocked
        // Zero when the user turned animations off, so the card still appears and
        // disappears - it just does so instantly.
        val statusCardMotion = if (settings.animationsEnabled) 220 else 0
        val (statusTitle, statusSubtitle, dotColor) = when (connState.status) {
            ConnectionStatus.DISCONNECTED -> Triple(
                "Disconnected",
                "Tap the ring to connect",
                RivoColors.MutedDot,
            )
            ConnectionStatus.CONNECTING -> Triple(
                "Establishing tunnel…",
                connState.connectionStage
                    ?.let { stage -> if (lockedActive) Redactor.scrubLockedStage(stage) else stage }
                    ?: "Authenticating and negotiating keys",
                RivoColors.PrimaryPurple,
            )
            ConnectionStatus.CONNECTED -> Triple(
                "Protected connection",
                if (lockedActive) {
                    // Saying "Locked configuration" here told anyone holding the
                    // phone that this is a locked file — and, by contrast, that
                    // any other file would show its address.
                    "Encrypted tunnel is active"
                } else {
                    connState.activeHost ?: selectedConfig?.safeSummary ?: "Tunnel active"
                },
                RivoColors.Success,
            )
            ConnectionStatus.RECONNECTING -> Triple(
                "Reconnecting…",
                "Network changed — rebuilding tunnel",
                RivoColors.Warning,
            )
            ConnectionStatus.DISCONNECTING -> Triple(
                "Disconnecting…",
                "Closing sessions",
                RivoColors.MutedDot,
            )
            ConnectionStatus.FAILED -> Triple(
                "Connection failed",
                // The card is the only place a failure is reported now, so it
                // must not be dismissable: a toast you can swipe away is how a
                // failed tunnel gets forgotten about. It clears when the user
                // connects again, which is the only honest way to clear it.
                // A locked file still explains itself — but without naming the
                // protocol the lock exists to hide.
                connState.errorMessage
                    ?.takeIf { it.isNotBlank() }
                    ?.let { reason -> if (lockedActive) Redactor.scrubLockedStage(reason) else reason }
                    ?: "Tap the ring to try again",
                RivoColors.Error,
            )
            ConnectionStatus.BLOCKED -> Triple(
                "Kill switch — traffic blocked",
                connState.errorMessage
                    ?.takeIf { it.isNotBlank() }
                    ?.let { reason -> if (lockedActive) Redactor.scrubLockedStage(reason) else reason }
                    ?: "Tap ring to reconnect or disconnect",
                RivoColors.Error,
            )
        }
        // Connected is the moment to get out of the way: the blob turns green and
        // breathes, the name stays in the "Selected configuration" row, and the
        // card would only repeat it. Disconnected is the same story — the ring
        // already says CONNECT. The card earns its space only where it is the one
        // place the user learns something: a live stage, a failure, a kill-switch
        // block, or the file name of a locked configuration while it links.
        val showStatusCard = connState.status != ConnectionStatus.DISCONNECTED &&
            connState.status != ConnectionStatus.CONNECTED
        // Never print the protocol for a locked configuration: the engine and the
        // config both know it, the user deliberately must not.
        val showProtocolBadge = !lockedActive &&
            (connState.activeProtocol != null || selectedConfig != null)

        // A locked file shows only the name its sender typed — never a stage, a
        // host, or a protocol, because the engine's stage words ("Verifying SSH
        // host key") name the one thing the lock exists to hide.
        val lockedConnecting = lockedActive &&
            (connState.status == ConnectionStatus.CONNECTING ||
                connState.status == ConnectionStatus.RECONNECTING)
        val cardTitle = if (lockedConnecting) {
            (connectedOrSelected?.name ?: connState.activeConfigName ?: "Protected").ifBlank {
                "Protected"
            }
        } else {
            statusTitle
        }
        val cardSubtitle = if (lockedConnecting) {
            if (connState.status == ConnectionStatus.RECONNECTING) "Reconnecting…" else "Connecting…"
        } else {
            statusSubtitle
        }

        // The card slides in and out rather than appearing: a failure arriving
        // between frames made Home look like it had re-laid itself out, which
        // reads as a glitch rather than as news. It keeps its slot in the layout
        // (animateContentSize on the column) so the ring below does not jump.
        AnimatedVisibility(
            visible = showStatusCard,
            enter = expandVertically(
                animationSpec = tween(statusCardMotion, easing = RivoEasing),
                expandFrom = Alignment.Top,
            ) + fadeIn(tween(statusCardMotion, easing = RivoEasing)),
            exit = shrinkVertically(
                animationSpec = tween(statusCardMotion, easing = RivoEasing),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(tween(statusCardMotion / 2, easing = RivoEasing)),
        ) {
            GlassCard(
                cornerRadius = 20.dp,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_status_card"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDot(color = dotColor)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = cardTitle,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = RivoColors.PrimaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = cardSubtitle,
                            fontSize = 12.sp,
                            color = RivoColors.SecondaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (showProtocolBadge) {
                        Spacer(modifier = Modifier.width(8.dp))
                        ProtocolBadge(selectedConfig?.badgeLabel ?: (connState.activeProtocol ?: VpnProtocol.DNSTT).displayName)
                    }
                }
            }
        }

        // 5.4 Glowing Ring Button
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            GlowingRingButton(
                status = connState.status,
                // Read the ambient switch too, so the ring cannot disagree with
                // the rest of the app if a screen is ever hosted somewhere that
                // does not provide the same setting.
                animationsEnabled = settings.animationsEnabled && motion().enabled,
                onClick = ::handleRingTap,
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 5.5 Selected configuration row
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .clickable(onClick = onOpenConfigsTab)
                .testTag("home_selected_config_row"),
            shape = RoundedCornerShape(18.dp),
            color = RivoColors.Card,
            border = BorderStroke(1.dp, RivoColors.Border),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(RivoColors.SoftPurple),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.VpnLock,
                        contentDescription = null,
                        tint = RivoColors.PrimaryPurple,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Selected configuration",
                        fontSize = 11.sp,
                        color = RivoColors.SecondaryText,
                    )
                    Text(
                        // A locked file's name is the one thing it *may* show:
                        // the sender typed it, and it is what the recipient
                        // recognises. Everything else about it stays hidden.
                        text = selectedConfig?.name ?: "None — import a .rivo file",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = RivoColors.PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open Configs",
                    tint = RivoColors.SecondaryText,
                )
            }
        }

        // The sender's note is the reason the file was shared at all, so it shows
        // on every connected session, not once and never again — and it sits
        // directly under "Selected configuration", so the screen still opens with
        // the ring. It is the same card the import dialog and the Export preview
        // draw, so the three can never disagree.
        val activeMessage = connectedOrSelected?.sourceMessage?.trim()?.takeIf { it.isNotEmpty() }
        val activeLink = connectedOrSelected?.sourceLink?.trim().orEmpty()
        // Files saved before the label existed carry none, so the button is named
        // after the destination ("Join channel" for t.me) rather than printing a
        // URL the recipient would have to copy by hand.
        val activeLabel = connectedOrSelected?.sourceLinkLabel.orEmpty().ifBlank {
            MessagePreset(
                id = "home",
                message = activeMessage.orEmpty(),
                link = activeLink,
            ).buttonLabel()
        }
        if (isConnected && activeMessage != null) {
            // Wrapped rather than tagged in place: the card owns its own
            // "sender_message_card" tag (the import dialog and the Export
            // preview are addressed by it), and two tags on one layout node
            // collapse into one — which is how a test could scroll to this
            // block and still not find the card inside it.
            Box(
                modifier = Modifier
                    .padding(top = 12.dp)
                    .testTag("home_export_message_bar"),
            ) {
                SenderMessageCard(
                    message = activeMessage,
                    link = activeLink,
                    label = activeLabel,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 5.6 Four stat tiles
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatTile(
                icon = Icons.Filled.ArrowDownward,
                iconTint = RivoColors.PrimaryPurple,
                count = if (isConnected) connState.speedDownBps else null,
                text = Formatters.formatSpeed(0L),
                formatter = Formatters::formatSpeed,
                label = "Download",
                modifier = Modifier.weight(1f),
            )
            StatTile(
                icon = Icons.Filled.ArrowUpward,
                iconTint = RivoColors.SecondaryPurple,
                count = if (isConnected) connState.speedUpBps else null,
                text = Formatters.formatSpeed(0L),
                formatter = Formatters::formatSpeed,
                label = "Upload",
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatTile(
                icon = Icons.Filled.Timer,
                iconTint = RivoColors.Warning,
                // A clock must not count up smoothly: it ticks. Only the seconds
                // value is passed through, so the visible text is exactly the
                // elapsed time and never an interpolated fraction of a second.
                count = if (isConnected) {
                    connState.sessionStartedAt?.let { (nowSeconds - it / 1000L).coerceAtLeast(0L) }
                } else {
                    null
                },
                text = durationText,
                formatter = Formatters::formatDuration,
                label = "Duration",
                modifier = Modifier.weight(1f),
            )
            StatTile(
                icon = Icons.Filled.Speed,
                iconTint = RivoColors.Success,
                count = if (isConnected && connState.pingMs >= 0L) connState.pingMs else null,
                text = "—",
                formatter = Formatters::formatPing,
                label = "Ping",
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 5.7 Live throughput glass card
        GlassCard(
            cornerRadius = 22.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RivoSectionLabel("Live throughput")
                Text(
                    text = "↓ ${Formatters.formatBytes(connState.bytesDown)}   ↑ ${Formatters.formatBytes(connState.bytesUp)}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RivoColors.SecondaryText,
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            ThroughputGraph(
                samples = throughputSamples,
                isConnected = isConnected,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 5.8 Connection details glass card
        val publicIpDisplay = when {
            !isConnected -> "—"
            connState.publicIp.isNullOrBlank() -> "Resolving…"
            else -> connState.publicIp!!
        }
        val canCopyIp = isConnected &&
            !connState.publicIp.isNullOrBlank() &&
            connState.publicIp != "Resolving…" &&
            connState.publicIp != "Unavailable"

        GlassCard(
            cornerRadius = 22.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            RivoSectionLabel("Connection details")
            Spacer(modifier = Modifier.height(6.dp))
            DetailRow(
                label = "Public IP",
                value = publicIpDisplay,
                trailingContent = if (canCopyIp) {
                    {
                        IconButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Public IP", publicIpDisplay))
                                say("Public IP copied")
                            },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = "Copy public IP",
                                tint = RivoColors.PrimaryPurple,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                } else null,
            )
            if (!lockedActive) {
                HorizontalDivider(color = RivoColors.Hairline)
                DetailRow(
                    label = "Protocol",
                    value = (connState.activeProtocol ?: selectedConfig?.protocol)?.displayName ?: "—",
                )
                HorizontalDivider(color = RivoColors.Hairline)
                DetailRow(
                    label = "Server",
                    value = connState.activeHost ?: selectedConfig?.safeSummary ?: "—",
                )
            }
            HorizontalDivider(color = RivoColors.Hairline)
            DetailRow(
                label = "Ping / latency",
                value = if (isConnected) Formatters.formatPing(connState.pingMs) else "—",
            )
            HorizontalDivider(color = RivoColors.Hairline)
            DetailRow(
                label = "MTU",
                value = "${settings.mtu}",
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 5.9 Recent connections
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RivoSectionLabel("Recent connections")
            Text(
                text = "View all",
                color = RivoColors.PrimaryPurple,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenHistory)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        val recentThree = history.take(3)
        GlassCard(
            cornerRadius = 20.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (recentThree.isEmpty()) {
                Text(
                    text = "No sessions recorded yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = RivoColors.SecondaryText,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                recentThree.forEachIndexed { index, item ->
                    val ok = item.result == HistoryResult.SUCCESS || item.result == HistoryResult.STOPPED
                    val totalBytes = item.bytesDown + item.bytesUp
                    val shortDate = Formatters.formatDateTime(item.startedAt).take(12)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.Error,
                            contentDescription = null,
                            tint = if (ok) RivoColors.Success else RivoColors.Error,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.configName,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = RivoColors.PrimaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${item.protocolLabel} · ${Formatters.formatDuration(item.durationSeconds)} · ⇅${Formatters.formatBytes(totalBytes)}",
                                fontSize = 11.sp,
                                color = RivoColors.SecondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = shortDate,
                            fontSize = 11.sp,
                            color = RivoColors.SecondaryText,
                        )
                    }
                    if (index < recentThree.lastIndex) {
                        HorizontalDivider(color = RivoColors.Hairline)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 5.10 Connection logs shortcut row
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .clickable(onClick = onOpenLogs),
            shape = RoundedCornerShape(18.dp),
            color = RivoColors.Card,
            border = BorderStroke(1.dp, RivoColors.Border),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(RivoColors.SoftPurple),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.History,
                        contentDescription = null,
                        tint = RivoColors.PrimaryPurple,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Connection logs",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = RivoColors.PrimaryText,
                    )
                    Text(
                        text = "Live engine and tunnel events",
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open Logs",
                    tint = RivoColors.SecondaryText,
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
        }

    }
}

/** Footprint of the connect control, including the orbit. */
private val RING_BOX = 244.dp

// Float maths in the blob shader: Math.PI is a Double, and mixing the two in one
// expression is a compile error, not a rounding choice.
private const val PI_F = Math.PI.toFloat()
private const val TWO_PI = (Math.PI * 2).toFloat()

@Composable
private fun GlowingRingButton(
    status: ConnectionStatus,
    animationsEnabled: Boolean,
    onClick: () -> Unit,
) {
    // Timings, written down rather than invented at the call site, so the build
    // can be held against the design preview in branding/orbit-blob-final.html.
    val orbitDurationMs = when {
        !animationsEnabled -> 600_000
        status == ConnectionStatus.CONNECTING || status == ConnectionStatus.RECONNECTING -> 900
        status == ConnectionStatus.FAILED || status == ConnectionStatus.BLOCKED -> 5_000
        else -> 2_400
    }
    val breatheDurationMs = when {
        !animationsEnabled -> 600_000
        status == ConnectionStatus.CONNECTING || status == ConnectionStatus.RECONNECTING -> 1_600
        else -> 3_400
    }
    val morphDurationMs = 5_000

    val infiniteTransition = rememberInfiniteTransition(label = "orbit")
    val spin by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = orbitDurationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orbitSpin",
    )
    val breathe by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = breatheDurationMs, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "blobBreathe",
    )
    val morph by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = morphDurationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "blobMorph",
    )

    val connected = status == ConnectionStatus.CONNECTED
    val failed = status == ConnectionStatus.FAILED || status == ConnectionStatus.BLOCKED
    val busy = status == ConnectionStatus.CONNECTING || status == ConnectionStatus.RECONNECTING

    // Connected: the track and all three satellites are gone. There is no closing
    // ring — a green circle was tried and rejected, and once the status card is
    // hidden the blob is the only thing left to say "you are up", so the blob
    // itself turns green and keeps breathing.
    val orbitAlpha by animateFloatAsState(
        targetValue = if (connected) 0f else 1f,
        animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing),
        label = "orbitFade",
    )

    val blobColor = when {
        connected -> RivoColors.Success
        failed -> RivoColors.Error
        busy -> RivoColors.PrimaryPurple
        status == ConnectionStatus.DISCONNECTING -> RivoColors.MutedDot
        else -> RivoColors.PrimaryPurple
    }
    val blobGlow = when {
        connected -> RivoColors.SuccessSecondary
        failed -> RivoColors.ErrorSecondary
        else -> RivoColors.PrimaryPurpleLight
    }

    // A short shake on failure, then still: an endless shake reads as a stuck
    // animation, and the RETRY label already says what to do.
    val shakeOffsetPx = if (failed && animationsEnabled) {
        sin(morph * TWO_PI * 6f) * 7f * (1f - morph.coerceAtLeast(0.5f)) * 2f
    } else {
        0f
    }

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .size(RING_BOX)
            .testTag("home_ring_button")
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = this.center
            val minDim = size.minDimension
            val trackRadius = minDim * 0.46f

            // ---- orbit: one faint track, three satellites at different speeds
            if (orbitAlpha > 0.01f) {
                drawCircle(
                    color = RivoColors.PrimaryPurple.copy(alpha = 0.16f * orbitAlpha),
                    radius = trackRadius,
                    center = center,
                    style = Stroke(width = 1.6.dp.toPx()),
                )
                val satellites = listOf(
                    Triple(5.2.dp, spin, RivoColors.PrimaryPurple),
                    Triple(3.6.dp, -spin * 1.4f, RivoColors.SecondaryPurple),
                    Triple(2.6.dp, spin * 0.78f, RivoColors.PrimaryPurpleLight),
                )
                satellites.forEach { (radiusDp, degrees, color) ->
                    val theta = Math.toRadians(degrees.toDouble())
                    drawCircle(
                        color = color.copy(alpha = orbitAlpha),
                        radius = radiusDp.toPx(),
                        center = Offset(
                            x = center.x + (trackRadius * cos(theta)).toFloat(),
                            y = center.y + (trackRadius * sin(theta)).toFloat(),
                        ),
                    )
                }
            }

            // ---- blob: a soft body whose outline never repeats exactly
            val blobRadius = minDim * 0.155f *
                (1f + 0.045f * sin(breathe * PI_F) + 0.02f * sin(morph * TWO_PI))
            val glowRadius = blobRadius * 1.55f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        blobGlow.copy(alpha = 0.20f),
                        blobGlow.copy(alpha = 0f),
                    ),
                    center = center + Offset(shakeOffsetPx, 0f),
                    radius = glowRadius,
                ),
                radius = glowRadius,
                center = center + Offset(shakeOffsetPx, 0f),
            )
            val path = Path()
            val steps = 72
            for (i in 0..steps) {
                val t = (i.toFloat() / steps) * TWO_PI
                // Third and fifth harmonics: enough irregularity to look organic,
                // not enough to look like a broken circle.
                val r = blobRadius * (
                    1f +
                        0.05f * sin(3f * t + morph * TWO_PI) +
                        0.03f * sin(5f * t - morph * 1.6f * TWO_PI)
                    )
                val x = center.x + shakeOffsetPx + r * cos(t)
                val y = center.y + shakeOffsetPx + r * sin(t)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(
                path = path,
                brush = Brush.linearGradient(
                    colors = listOf(blobColor, blobGlow),
                    start = center - Offset(blobRadius, blobRadius),
                    end = center + Offset(blobRadius, blobRadius),
                ),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.PowerSettingsNew,
                contentDescription = ringLabel(status),
                tint = Color.White,
                modifier = Modifier.size(34.dp),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = ringLabel(status),
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 2.sp,
            )
        }
    }
}

/** The word on the blob. One place, so screen readers and the label agree. */
private fun ringLabel(status: ConnectionStatus): String = when (status) {
    ConnectionStatus.DISCONNECTED -> "CONNECT"
    ConnectionStatus.CONNECTING -> "LINKING"
    ConnectionStatus.CONNECTED -> "ACTIVE"
    ConnectionStatus.RECONNECTING -> "RELINKING"
    ConnectionStatus.DISCONNECTING -> "CLOSING"
    ConnectionStatus.FAILED -> "RETRY"
    ConnectionStatus.BLOCKED -> "BLOCKED"
}

@Composable
private fun StatTile(
    icon: ImageVector,
    iconTint: Color,
    /**
     * The number to show, when it is a number. A Long rather than a String on
     * purpose: a formatted String cannot be animated between values (there is no
     * "half way between 1.2 MB/s and 2.8 MB/s" on screen), but the underlying
     * counts can be. Pass null for values that are text ("—" before a session
     * exists) and [text] is used instead.
     */
    count: Long? = null,
    text: String? = null,
    formatter: (Long) -> String = { it.toString() },
    label: String,
    modifier: Modifier = Modifier,
) {
    // Only the *display* travels; the real value is whatever the state holds.
    // This matters in this app specifically: the app's whole job is to report
    // true numbers, so a counter that animates must land exactly on the measured
    // value and never invent an intermediate reading that was never observed.
    // It starts at the first value it sees, so opening Home does not count up
    // from zero as if traffic had just started.
    var shown by remember { mutableStateOf<Long?>(count) }
    // Read outside LaunchedEffect: motion() is @Composable, and inside the
    // effect it would be a composable call from a coroutine.
    val numberMotion = motion().number
    LaunchedEffect(count, numberMotion) {
        val target = count
        if (target == null) {
            shown = null
        } else if (shown == null) {
            shown = target
        } else {
            // Long has no built-in VectorConverter, hence the explicit one; the
            // counter still lands exactly on the measured value because the last
            // frame is the target itself.
            animate(
                initialValue = (shown ?: target).toFloat(),
                targetValue = target.toFloat(),
                animationSpec = tween(numberMotion, easing = RivoEasing),
            ) { value, _ -> shown = value.roundToLong() }
        }
    }
    val display = shown?.let(formatter) ?: text.orEmpty()
    val value = display
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = RivoColors.Card,
        border = BorderStroke(1.dp, RivoColors.Border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconTint.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = value,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = label,
                    fontSize = 10.sp,
                    color = RivoColors.SecondaryText,
                )
            }
        }
    }
}

@Composable
private fun ThroughputGraph(
    samples: List<Long>,
    isConnected: Boolean,
    modifier: Modifier = Modifier,
) {
    if (samples.size < 2) {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (isConnected) "Gathering samples…" else "Active traffic appears here",
                style = MaterialTheme.typography.bodySmall,
                color = RivoColors.SecondaryText,
            )
        }
        return
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val padTop = 8.dp.toPx()
        val padBottom = 8.dp.toPx()
        val usableH = (h - padTop - padBottom).coerceAtLeast(1f)

        // 3 faint horizontal grid lines
        for (i in 1..3) {
            val y = padTop + (usableH * i / 4f)
            drawLine(
                color = RivoColors.Border.copy(alpha = 0.7f),
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1.dp.toPx(),
            )
        }

        val maxVal = (samples.maxOrNull() ?: 1L).coerceAtLeast(1024L).toFloat()
        val count = samples.size
        val stepX = w / (count - 1).coerceAtLeast(1)

        val points = samples.mapIndexed { idx, v ->
            val x = idx * stepX
            val norm = (v.toFloat() / maxVal).coerceIn(0f, 1f)
            val y = padTop + usableH * (1f - norm)
            Offset(x, y)
        }

        val linePath = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val curr = points[i]
                val midX = (prev.x + curr.x) / 2f
                cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
            }
        }

        val fillPath = Path().apply {
            addPath(linePath)
            lineTo(points.last().x, h)
            lineTo(points.first().x, h)
            close()
        }

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    RivoColors.PrimaryPurple.copy(alpha = 0.32f),
                    RivoColors.PrimaryPurple.copy(alpha = 0.02f),
                ),
                startY = padTop,
                endY = h,
            ),
        )
        drawPath(
            path = linePath,
            color = RivoColors.PrimaryPurple,
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}
